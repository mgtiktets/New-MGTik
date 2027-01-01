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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import ps.mgtik.hotspot.ui.designsystem.ActiveFilterChips
import ps.mgtik.hotspot.ui.designsystem.FilterGroup
import ps.mgtik.hotspot.ui.designsystem.FilterOption
import ps.mgtik.hotspot.ui.designsystem.FilterSelection
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsingHeaderLayout
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterSheet
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.designsystem.activeFilters
import ps.mgtik.hotspot.ui.designsystem.rememberCollapsingHeaderState
import ps.mgtik.hotspot.ui.designsystem.rememberFilterSelection
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PF_STATUS = "pfStatus"
private const val PF_CATEGORY = "pfCategory"
private const val PF_CLASS = "pfClass"

/**
 * S17_ProfilesScreen - مركز إدارة الباقات (§8).
 * - الإنشاء والحذف تنفَّذان على الراوتر ثم السحابة (انظر ProfileRepositoryImpl)، والأخطاء تظهر للمستخدم.
 * - كل النصوص من strings.xml (ar/en)؛ الأرقام والسرعات تُعرض LTR داخل واجهة RTL.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S17_ProfilesScreen(
    viewModel: ProfilesViewModel,
    onBack: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenClassifications: () -> Unit,
    onOpenUmProfiles: () -> Unit,
    onOpenUmLimitations: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // البحث والفلاتر وموضع التمرير تبقى عند التنقل وإعادة إنشاء الشاشة
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selection by rememberFilterSelection()
    var showFilterSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()

    LaunchedEffect(state.successMessageResId) {
        state.successMessageResId?.let {
            snackbarHostState.showSnackbar(context.getString(it))
            viewModel.clearSuccessMessage()
        }
    }
    LaunchedEffect(state.errorMessageResId) {
        state.errorMessageResId?.let {
            snackbarHostState.showSnackbar(context.getString(it))
            viewModel.clearErrorMessage()
        }
    }

    val statusGroup = FilterGroup(
        id = PF_STATUS, title = stringResource(R.string.profile_filter_group_status),
        options = ProfileStatus.entries.map { s ->
            FilterOption(s.name, stringResource(
                when (s) {
                    ProfileStatus.ACTIVE -> R.string.profile_status_synced
                    ProfileStatus.MISSING -> R.string.profile_status_missing
                    ProfileStatus.ARCHIVED -> R.string.profile_status_archived
                    ProfileStatus.DISABLED -> R.string.profile_status_disabled
                }
            ))
        }
    )
    val categoryGroup = FilterGroup(
        id = PF_CATEGORY, title = stringResource(R.string.profile_filter_group_category), searchable = true,
        options = state.categories.map { c ->
            FilterOption(c.id, (if (isRtl) c.nameAr else c.nameEn).ifBlank { c.nameAr.ifBlank { c.nameEn } })
        }
    )
    val classificationGroup = FilterGroup(
        id = PF_CLASS, title = stringResource(R.string.profile_filter_group_classification),
        options = state.classifications.map { c ->
            FilterOption(c.key, (if (isRtl) c.nameAr else c.nameEn).ifBlank { c.nameAr.ifBlank { c.nameEn } })
        }
    )
    val groups = listOfNotNull(statusGroup, categoryGroup.takeIf { it.options.isNotEmpty() }, classificationGroup.takeIf { it.options.isNotEmpty() })
    val activeChips = activeFilters(groups, selection)
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    // داخل المجموعة OR وبين المجموعات AND
    val filteredProfiles = remember(state.profiles, searchQuery, selection) {
        val q = searchQuery.trim()
        val st = selection.keys(PF_STATUS)
        val cat = selection.keys(PF_CATEGORY)
        val cls = selection.keys(PF_CLASS)
        state.profiles.filter { m ->
            val p = m.profile
            (q.isEmpty() || p.displayNameAr.contains(q, true) || p.displayNameEn.contains(q, true) || p.linkedProfileName.contains(q, true)) &&
                (st.isEmpty() || p.status.name in st) &&
                (cat.isEmpty() || p.categoryId in cat) &&
                (cls.isEmpty() || p.classificationKey in cls)
        }
    }
    val isFiltering = searchQuery.isNotBlank() || !selection.isEmpty

    if (showFilterSheet) {
        MgtikFilterSheet(
            groups = groups,
            initial = selection,
            onApply = { selection = it },
            onDismiss = { showFilterSheet = false }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.profile_title_speed_control),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        state.lastSyncTime?.let {
                            Text(
                                text = stringResource(
                                    R.string.profile_last_sync,
                                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                // زر المزامنة ثابت في شريط العنوان (يمين/نهاية الشاشة): لا يتحرك مع التمرير ولا يختفي مع انكماش الرأس
                actions = {
                    IconButton(onClick = viewModel::syncWithRouter, enabled = !state.isSyncingRouter) {
                        if (state.isSyncingRouter) MgtikSpinner(Modifier.size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                        else Icon(Icons.Rounded.Sync, contentDescription = stringResource(R.string.profile_btn_sync))
                    }
                }
            )
        }
    ) { padding ->
        MgtikCollapsingHeaderLayout(
            state = headerState,
            listState = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            header = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    if (!isOnline) MgtikOfflineBanner(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM))
                    if (state.limitationConflicts.isNotEmpty()) {
                        Card(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text(stringResource(R.string.limconf_banner, state.limitationConflicts.size), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                androidx.compose.material3.TextButton(onClick = viewModel::openLimitationConflicts) { Text(stringResource(R.string.limconf_review)) }
                            }
                        }
                    }
                    ProfilesActionsSection(
                        onOpenCategories = onOpenCategories,
                        onOpenClassifications = onOpenClassifications,
                        onOpenUmProfiles = onOpenUmProfiles,
                        onOpenUmLimitations = onOpenUmLimitations,
                        onAdd = viewModel::openCreateDialog
                    )
                    Column(
                        Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceSM),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text(stringResource(R.string.profile_search_placeholder)) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(Dimens.RadiusMD),
                                singleLine = true
                            )
                            FilledTonalIconButton(
                                onClick = { showFilterSheet = true },
                                modifier = Modifier.semantics { contentDescription = filterDesc }
                            ) {
                                BadgedBox(badge = { if (selection.activeCount > 0) Badge { Text(selection.activeCount.toString()) } }) {
                                    Icon(Icons.Default.Tune, contentDescription = null)
                                }
                            }
                        }
                        ActiveFilterChips(
                            filters = activeChips,
                            onRemove = { f -> selection = selection.remove(f.groupId, f.key) },
                            onClearAll = { selection = FilterSelection() }
                        )
                        if (state.profiles.isNotEmpty()) {
                            SummaryBanner(count = filteredProfiles.size, catCount = state.categories.size)
                        }
                    }
                }
            }
        ) { headerHeight ->
            when {
                state.isLoading && state.profiles.isEmpty() ->
                    Box(Modifier.fillMaxSize().padding(top = headerHeight, start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding)) {
                        MgtikSkeletonList()
                    }
                state.profiles.isEmpty() ->
                    Box(Modifier.fillMaxSize().padding(top = headerHeight)) { EmptyProfilesContent() }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                        top = headerHeight + Dimens.SpaceSM, bottom = Dimens.SpaceLG
                    ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
                ) {
                    if (filteredProfiles.isEmpty()) {
                        item(key = "empty_filtered") {
                            MgtikEmptyStateWithAction(
                                icon = Icons.Default.SearchOff,
                                title = stringResource(R.string.ds_empty_filtered_title),
                                hint = stringResource(R.string.ds_empty_filtered_hint),
                                actionLabel = if (isFiltering) stringResource(R.string.ds_empty_clear_filters) else null,
                                onAction = if (isFiltering) ({ searchQuery = ""; selection = FilterSelection() }) else null,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        items(filteredProfiles, key = { it.profile.id }, contentType = { "profile" }) { uiModel ->
                            ProfileCard(
                                uiModel = uiModel,
                                category = state.categories.firstOrNull { it.id == uiModel.profile.categoryId },
                                lastSequence = state.sequences[uiModel.profile.id] ?: 0L,
                                onDelete = viewModel::requestDelete,
                                onResetSequence = viewModel::requestSequenceReset,
                                onSetStatus = viewModel::setProfileStatus,
                                onChangeReference = viewModel::openReferenceChange,
                                onEdit = viewModel::openEdit,
                                onOpen = { onOpenProfile(it.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.showLimitationConflicts && state.limitationConflicts.isNotEmpty()) {
        LimitationConflictsDialog(
            conflicts = state.limitationConflicts,
            resolvingProfileId = state.resolvingConflictProfileId,
            onResolve = viewModel::resolveLimitationConflict,
            onDismiss = viewModel::dismissLimitationConflicts
        )
    }
    if (state.showCreateDialog) {
        CreateProfileDialog(
            categories = state.categories,
            classifications = state.classifications,
            validationErrors = state.validationErrors,
            isSubmitting = state.isSubmitting,
            linkableProfiles = state.linkableRouterProfiles,
            linkableLoading = state.routerProfilesLoading,
            linkableErrorResId = state.routerProfilesErrorResId,
            routerLimitationNames = state.routerLimitationNames,
            onReloadLinkable = viewModel::loadRouterProfiles,
            onFieldEdited = viewModel::clearFieldError,
            onDismiss = viewModel::closeCreateDialog,
            onSubmit = viewModel::createProfile
        )
    }

    ProfileActionDialogs(state = state, viewModel = viewModel)
}

/**
 * القسم العلوي: أزرار الإدارة السريعة كبطاقات (أيقونة + عنوان) بدل أيقونات شريط العنوان.
 * ثابت فوق القائمة فتبقى «إضافة باقة» والإدارة متاحة حتى عند خلوّ القائمة؛ «المزامنة» زر مستقل ثابت في شريط العنوان.
 */
@Composable
private fun ProfilesActionsSection(
    onOpenCategories: () -> Unit,
    onOpenClassifications: () -> Unit,
    onOpenUmProfiles: () -> Unit,
    onOpenUmLimitations: () -> Unit,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceMD),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        ProfilesActionCard(Icons.Rounded.Add, stringResource(R.string.profile_btn_add), onAdd, emphasized = true)
        ProfilesActionCard(Icons.Default.Category, stringResource(R.string.profile_cat_title), onOpenCategories)
        ProfilesActionCard(Icons.Default.Class, stringResource(R.string.profile_class_title), onOpenClassifications)
        ProfilesActionCard(Icons.Default.Tune, stringResource(R.string.um_pkg_icon_profiles), onOpenUmProfiles)
        ProfilesActionCard(Icons.Rounded.Speed, stringResource(R.string.um_pkg_icon_limitations), onOpenUmLimitations)
    }
}

@Composable
private fun ProfilesActionCard(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
    emphasized: Boolean = false
) {
    val container = if (emphasized) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val tint = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .width(104.dp)
            .height(92.dp)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceMD),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM, Alignment.CenterVertically)
        ) {
            Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                if (loading) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                else Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * نوافذ إجراءات الباقة (تصفير العدّاد، التعديل، تغيير المرجع، الحذف): مصدر واحد تعرضه قائمة الباقات وصفحة تفاصيل الباقة
 * فلا يتكرر منطق الإجراءات ولا تختلف نتائجها بين الشاشتين.
 */
@Composable
internal fun ProfileActionDialogs(state: ps.mgtik.hotspot.ui.viewmodel.ProfilesUiState, viewModel: ProfilesViewModel) {
    state.profilePendingSequenceReset?.let { profile ->
        ResetSequenceDialog(
            profile = profile,
            lastSequence = state.sequences[profile.id] ?: 0L,
            isResetting = state.isResettingSequence,
            onConfirm = viewModel::confirmSequenceReset,
            onDismiss = viewModel::dismissSequenceReset
        )
    }

    state.editProfile?.let { p ->
        EditProfileDialog(
            profile = p,
            categories = state.categories,
            classifications = state.classifications,
            isSaving = state.isSavingEdit,
            onSave = viewModel::saveEdit,
            onDismiss = viewModel::closeEdit
        )
    }

    state.referenceProfile?.let { p ->
        ReferenceChangeDialog(
            profile = p,
            options = state.referenceOptions,
            usedNames = state.profiles.filter { it.profile.id != p.id }.map { it.profile.linkedProfileName },
            impact = state.referenceImpact,
            isChecking = state.isCheckingReference,
            isApplying = state.isApplyingReference,
            errorResId = state.referenceErrorResId,
            onInputChanged = viewModel::onReferenceInputChanged,
            onCheck = viewModel::previewReference,
            onConfirm = viewModel::confirmReferenceChange,
            onDismiss = viewModel::closeReferenceChange
        )
    }

    state.profilePendingDelete?.let { profile ->
        DeleteProfileDialog(
            profile = profile,
            usage = state.usage[profile.id],
            isDeleting = state.isDeleting,
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::dismissDelete
        )
    }
}

@Composable
private fun SummaryBanner(count: Int, catCount: Int) {
    Card(
        shape = RoundedCornerShape(Dimens.RadiusMD),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(Dimens.SpaceMD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Dimens.IconSizeMedium))
            Text(
                text = stringResource(R.string.profile_summary_banner, count, catCount),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
private fun ProfileCard(
    uiModel: ProfileUiModel,
    category: ProfileCategory?,
    lastSequence: Long,
    onDelete: (Profile) -> Unit,
    onResetSequence: (Profile) -> Unit,
    onSetStatus: (Profile, ProfileStatus) -> Unit,
    onChangeReference: (Profile) -> Unit,
    onEdit: (Profile) -> Unit,
    onOpen: (Profile) -> Unit
) {
    val profile = uiModel.profile
    var menuOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val displayName = (if (isRtl) profile.displayNameAr else profile.displayNameEn)
        .ifBlank { profile.displayNameAr.ifBlank { profile.displayNameEn } }
    val ltr = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)
    // السرعة والحدود المعروضة هي قيم الباقة نفسها (المصدر الوحيد للإعدادات التشغيلية)
    val rate = ProfileInputValidator.formatRateLimit(profile.rateLimitRxKbps, profile.rateLimitTxKbps)
    // السعر مصدره الفئة وحدها (لا حقل سعر في الباقة)
    val retail = category?.retailPriceMinor

    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.profile_detail_open)) { onOpen(profile) }
    ) {
        Column(modifier = Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = profile.linkedProfileName,
                        style = ltr,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(shape = RoundedCornerShape(Dimens.RadiusSM), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(
                        text = retail?.let { "${formatMoney(it)} ${category?.currency ?: LocalCurrencySymbol.current}" }
                            ?: stringResource(R.string.profile_price_unset),
                        style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Ltr),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXS)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Icon(Icons.Rounded.Speed, null, modifier = Modifier.size(Dimens.IconSizeSmall), tint = MaterialTheme.colorScheme.primary)
                        if (rate != null) {
                            Text(text = rate, style = ltr, fontWeight = FontWeight.Medium)
                        } else {
                            Text(text = stringResource(R.string.profile_rate_unlimited), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Icon(Icons.Rounded.People, null, modifier = Modifier.size(Dimens.IconSizeSmall), tint = MaterialTheme.colorScheme.secondary)
                        Text(
                            text = if (profile.sharedUnlimited) stringResource(R.string.profile_devices_unlimited)
                                   else stringResource(R.string.profile_devices_count, profile.sharedUsers),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    // العدّاد التسلسلي الدائم لأسماء المستخدمين (يملكه البروفايل): آخر رقم مستخدم + تصفير يدوي بعد تأكيد
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Text(
                            text = stringResource(R.string.profile_sequence_last_fmt, lastSequence),
                            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { onResetSequence(profile) }, enabled = lastSequence > 0L) {
                            Text(stringResource(R.string.profile_sequence_reset_btn), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    // قيود المدة/الحجم المطبَّقة على كل حساب جديد (تظهر فقط إن وُجد قيد)
                    if (profile.limitUptimeSeconds != null || profile.limitTransferBytes != null) {
                        Text(
                            text = stringResource(
                                R.string.profile_limits_summary_fmt,
                                formatLimitDuration(profile.limitUptimeSeconds),
                                formatLimitBytes(profile.limitTransferBytes)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    StatusBadge(status = profile.status)
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.profile_menu_actions))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (profile.status != ProfileStatus.ARCHIVED) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.profile_menu_edit)) },
                                    onClick = { menuOpen = false; onEdit(profile) }
                                )
                            }
                            if (profile.status != ProfileStatus.ARCHIVED) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.profile_menu_change_reference)) },
                                    onClick = { menuOpen = false; onChangeReference(profile) }
                                )
                            }
                            when (profile.status) {
                                ProfileStatus.ARCHIVED, ProfileStatus.DISABLED -> DropdownMenuItem(
                                    text = { Text(stringResource(R.string.profile_menu_restore)) },
                                    onClick = { menuOpen = false; onSetStatus(profile, ProfileStatus.ACTIVE) }
                                )
                                else -> Unit
                            }
                            if (profile.status == ProfileStatus.ACTIVE || profile.status == ProfileStatus.MISSING) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.profile_menu_disable)) },
                                    onClick = { menuOpen = false; onSetStatus(profile, ProfileStatus.DISABLED) }
                                )
                            }
                            if (profile.status != ProfileStatus.ARCHIVED) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.profile_menu_archive)) },
                                    onClick = { menuOpen = false; onSetStatus(profile, ProfileStatus.ARCHIVED) }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_btn_delete), color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; onDelete(profile) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatusBadge(status: ProfileStatus) {
    val color = when (status) {
        ProfileStatus.ACTIVE -> LocalMgtikExtendedColors.current.success
        ProfileStatus.MISSING -> MaterialTheme.colorScheme.error
        ProfileStatus.ARCHIVED -> MaterialTheme.colorScheme.outline
        ProfileStatus.DISABLED -> MaterialTheme.colorScheme.tertiary
    }
    val text = stringResource(
        when (status) {
            ProfileStatus.ACTIVE -> R.string.profile_status_synced
            ProfileStatus.MISSING -> R.string.profile_status_missing
            ProfileStatus.ARCHIVED -> R.string.profile_status_archived
            ProfileStatus.DISABLED -> R.string.profile_status_disabled
        }
    )

    Surface(
        shape = RoundedCornerShape(Dimens.RadiusPill),
        color = color.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.2f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
        ) {
            Box(modifier = Modifier.size(6.dp).background(color, RoundedCornerShape(Dimens.RadiusFull)))
            Text(text = text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyProfilesContent() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.Speed, null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.height(Dimens.SpaceLG))
        Text(
            text = stringResource(R.string.profile_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

