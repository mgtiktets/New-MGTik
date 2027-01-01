package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.notification.LevelFilter
import ps.mgtik.hotspot.domain.notification.NotificationListModel
import ps.mgtik.hotspot.domain.notification.TimeGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.runtime.derivedStateOf
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.viewmodel.NotificationViewModel
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll

/**
 * S20_NotificationCenterScreen - مركز الإشعارات والتنبيهات الموحد (§20).
 * تم التدقيق الهندسي:
 * 1. دعم تعدد اللغات (AR/EN) عبر Resource Bundle.
 * 2. فصل الاهتمامات عبر NotificationViewModel.
 * 3. معالجة حالات الاستثناء (فارغ/تحميل).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S20_NotificationCenterScreen(
    viewModel: NotificationViewModel,
    onOpenTarget: (type: String, id: String, tab: String?, refId: String?) -> Unit = { _, _, _, _ -> },
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showClearConfirm by remember { mutableStateOf(false) }

    // فشل تعليم/مسح الإشعارات: يُعرض مرة واحدة ثم يُستهلك
    val actionErrorText = state.actionErrorResId?.let { stringResource(it) }
    LaunchedEffect(state.actionErrorResId) {
        actionErrorText?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeActionError()
        }
    }

    if (showClearConfirm) {
        MgtikConfirmSheet(
            title = stringResource(R.string.notifications_clear_confirm_title),
            body = stringResource(R.string.notifications_clear_confirm_message),
            confirmLabel = stringResource(R.string.notifications_clear_confirm_action),
            cancelLabel = stringResource(R.string.notifications_dialog_cancel),
            destructive = true,
            onConfirm = { showClearConfirm = false; viewModel.clearAll() },
            onDismiss = { showClearConfirm = false }
        )
    }

    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            MgtikTopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(stringResource(R.string.notifications_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (state.notifications.isNotEmpty()) {
                        IconButton(onClick = { viewModel.markAllAsRead() }) {
                            Icon(Icons.Default.DoneAll, contentDescription = stringResource(R.string.notifications_mark_all_read))
                        }
                        IconButton(onClick = { viewModel.clearRead() }) {
                            Icon(Icons.Default.ClearAll, contentDescription = stringResource(R.string.notifications_clear_read))
                        }
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = stringResource(R.string.notifications_clear_all), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        }
    ) { padding ->
        val isOnline by rememberIsOnline()
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (!isOnline) MgtikOfflineBanner()
            when {
                state.isLoading -> MgtikSkeletonList(modifier = Modifier.padding(Dimens.ScreenHorizontalPadding))
                state.hasLoadError -> MgtikErrorState(
                    title = stringResource(R.string.notifications_load_error),
                    onRetry = { viewModel.retry() },
                    modifier = Modifier.fillMaxWidth()
                )
                state.notifications.isEmpty() -> MgtikEmptyStateWithAction(
                    icon = Icons.Default.NotificationsNone,
                    title = stringResource(R.string.notifications_empty),
                    modifier = Modifier.fillMaxWidth()
                )
                else -> {
                    val visible by remember(state.notifications, state.levelFilter, state.sourceFilter) {
                        derivedStateOf { NotificationListModel.filter(state.notifications, state.levelFilter, state.sourceFilter) }
                    }
                    val sources = remember(state.notifications) { NotificationListModel.presentSources(state.notifications) }
                    val groups = remember(visible) { NotificationListModel.group(visible, System.currentTimeMillis()) }
                    NotificationFilterBar(
                        level = state.levelFilter, source = state.sourceFilter, sources = sources,
                        onLevel = viewModel::setLevelFilter, onSource = viewModel::setSourceFilter
                    )
                    if (visible.isEmpty()) {
                        MgtikEmptyStateWithAction(
                            icon = Icons.Default.NotificationsNone,
                            title = stringResource(R.string.notifications_empty_filtered),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
                    ) {
                        groups.forEach { (group, items) ->
                            item(key = "hdr-$group", contentType = "header") {
                                Text(
                                    text = stringResource(groupLabel(group)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = Dimens.SpaceSM)
                                )
                            }
                            items(items, key = { it.id }, contentType = { "notification" }) { item ->
                                SwipeToDeleteNotification(
                                    item = item,
                                    onDelete = { viewModel.deleteNotification(item.id) },
                                    onClick = {
                                        if (!item.isRead) viewModel.markAsRead(item.id)
                                        val type = item.targetType
                                        val id = item.targetId
                                        if (ps.mgtik.hotspot.ui.navigation.isNotificationTargetOpenable(type, id)) {
                                            onOpenTarget(type.orEmpty(), id.orEmpty(), item.targetTab, item.refId)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun groupLabel(g: TimeGroup): Int = when (g) {
    TimeGroup.TODAY -> R.string.notifications_group_today
    TimeGroup.YESTERDAY -> R.string.notifications_group_yesterday
    TimeGroup.OLDER -> R.string.notifications_group_older
}

private fun levelFilterLabel(f: LevelFilter): Int = when (f) {
    LevelFilter.ALL -> R.string.notifications_filter_all
    LevelFilter.ERRORS -> R.string.notifications_filter_errors
    LevelFilter.WARNINGS -> R.string.notifications_filter_warnings
    LevelFilter.SUCCESS -> R.string.notifications_filter_success
    LevelFilter.INFO -> R.string.notifications_filter_info
}

private fun sourceLabel(s: NotificationSource): Int = when (s) {
    NotificationSource.APP -> R.string.notifications_source_app
    NotificationSource.ROUTEROS -> R.string.notifications_source_routeros
    NotificationSource.USER_MANAGER -> R.string.notifications_source_user_manager
    NotificationSource.HOTSPOT -> R.string.notifications_source_hotspot
    NotificationSource.FIRESTORE -> R.string.notifications_source_firestore
    NotificationSource.BACKUP -> R.string.notifications_source_backup
    NotificationSource.CLEANUP -> R.string.notifications_source_cleanup
    NotificationSource.BACKGROUND -> R.string.notifications_source_background
}

/** شريط مرشّحات: مستوى (دائم) ثم مصدر (للمصادر الموجودة فعلاً فقط). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationFilterBar(
    level: LevelFilter,
    source: NotificationSource?,
    sources: List<NotificationSource>,
    onLevel: (LevelFilter) -> Unit,
    onSource: (NotificationSource?) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            items(LevelFilter.values().toList(), key = { it.name }) { f ->
                FilterChip(selected = level == f, onClick = { onLevel(f) }, label = { Text(stringResource(levelFilterLabel(f))) })
            }
        }
        if (sources.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dimens.ScreenHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
            ) {
                item(key = "src-all") {
                    FilterChip(selected = source == null, onClick = { onSource(null) }, label = { Text(stringResource(R.string.notifications_filter_all_sources)) })
                }
                items(sources, key = { "src-" + it.name }) { src ->
                    FilterChip(selected = source == src, onClick = { onSource(src) }, label = { Text(stringResource(sourceLabel(src))) })
                }
            }
        }
    }
}

/** سحب أفقي (أي اتجاه) لحذف إشعار واحد؛ الحذف يتم عبر مستمع Firestore فيختفي العنصر تلقائياً. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteNotification(
    item: MgtikNotification,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value != SwipeToDismissBoxValue.Settled) onDelete()
            // لا نُبقي العنصر مُزاحاً: يعود لمكانه حتى يزيله مستمع Firestore، أو يبقى إن فشل الحذف
            false
        }
    )
    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Dimens.SpaceXL),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    ) {
        NotificationItemCard(item = item, onMarkRead = onClick)
    }
}

@Composable
fun NotificationItemCard(
    item: MgtikNotification,
    onMarkRead: () -> Unit
) {
    val containerColor = if (item.isRead) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                         else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
    val scheme = MaterialTheme.colorScheme
    // لون وأيقونة المستوى من ثيم التطبيق (لا ألوان ثابتة): الحرج/الخطأ = error، التحذير = tertiary، النجاح = primary، المعلومة = secondary
    val (accent, accentBg, icon) = when (item.level) {
        NotificationLevel.CRITICAL, NotificationLevel.ERROR -> Triple(scheme.onErrorContainer, scheme.errorContainer, Icons.Default.ErrorOutline)
        NotificationLevel.WARNING -> Triple(scheme.onTertiaryContainer, scheme.tertiaryContainer, Icons.Default.Warning)
        NotificationLevel.SUCCESS -> Triple(scheme.onPrimaryContainer, scheme.primaryContainer, Icons.Default.CheckCircle)
        NotificationLevel.INFO -> Triple(scheme.onSecondaryContainer, scheme.secondaryContainer,
            if (item.category == NotificationCategory.BILLING) Icons.Default.Receipt else Icons.Default.Info)
    }
    val timeText = remember(item.timestamp) {
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(item.timestamp))
    }

    Card(
        onClick = onMarkRead,
        shape = RoundedCornerShape(Dimens.RadiusMD),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        // الحرج مميّز بإطار
        border = if (item.level.isCritical) BorderStroke(2.dp, scheme.error) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(Dimens.SpaceLG),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(Dimens.RadiusSM),
                color = accentBg,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.padding(Dimens.SpaceSM),
                    tint = accent
                )
            }

            Spacer(modifier = Modifier.width(Dimens.SpaceLG))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.title,
                        fontWeight = if (item.isRead) FontWeight.Medium else FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.repeatCount > 1) {
                        Spacer(Modifier.width(Dimens.SpaceSM))
                        Text(
                            text = "×${item.repeatCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            if (!item.isRead) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .padding(start = Dimens.SpaceSM)
                ) {
                    Surface(shape = RoundedCornerShape(Dimens.RadiusFull), color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxSize()) {}
                }
            }
        }
    }
}

@Composable
fun NotificationsErrorView(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(Dimens.SpaceXXL),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.height(Dimens.SpaceLG))
        Text(
            text = stringResource(R.string.notifications_load_error),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(Dimens.SpaceLG))
        MgtikButton(
            text = stringResource(R.string.action_retry),
            onClick = onRetry
        )
    }
}

@Composable
fun EmptyNotificationsView(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.NotificationsNone,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
        )
        Spacer(modifier = Modifier.height(Dimens.SpaceLG))
        Text(
            text = stringResource(R.string.notifications_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
