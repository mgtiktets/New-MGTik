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
import androidx.compose.foundation.shape.RoundedCornerShape
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.theme.Dimens
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.hotspot.RestoreDraft
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.viewmodel.HotspotArchiveViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** سقف النسخ: الحافظة لا تتحمل نصوصاً ضخمة. */
private const val COPY_LIMIT = 2000

private fun time(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(ms))

private fun copyText(rows: List<HotspotArchiveEntity>): String =
    "username\tpassword\tprofile\tcomment\tlimit-uptime\tlimit-bytes-total\tbytes-in\tbytes-out\n" +
        rows.joinToString("\n") { e ->
            listOf(e.username, e.password, e.profile, e.comment, e.limitUptime, e.limitBytesTotal, e.bytesIn, e.bytesOut)
                .joinToString("\t") { it?.toString().orEmpty() }
        }

@Composable
private fun restoreReason(code: String): String = when (code) {
    RestoreDraft.NAME_REQUIRED -> stringResource(R.string.arch_err_name_required)
    RestoreDraft.NAME_EXISTS -> stringResource(R.string.arch_err_name_exists)
    RestoreDraft.PROFILE_MISSING -> stringResource(R.string.arch_err_profile_missing)
    RestoreDraft.PASSWORD_UNAVAILABLE -> stringResource(R.string.arch_err_password)
    else -> code
}

@Composable
internal fun ArchiveTab(vm: HotspotArchiveViewModel = hiltViewModel()) {
    val query by vm.query.collectAsState()
    val page by vm.items.collectAsState()
    val stats by vm.stats.collectAsState()
    val ui by vm.ui.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<HotspotArchiveEntity?>(null) }
    var review by remember { mutableStateOf<HotspotArchiveEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    var confirmRestore by remember { mutableStateOf<Set<String>?>(null) }
    var copyLimited by remember { mutableStateOf(false) }

    fun copy(ids: Collection<String>) {
        scope.launch {
            val rows = vm.rows(ids)
            copyLimited = rows.size > COPY_LIMIT
            clipboard.setText(AnnotatedString(copyText(rows.take(COPY_LIMIT))))
        }
    }

    val lTotal = stringResource(R.string.arch_stat_total)
    val lUp = stringResource(R.string.hotspot_field_upload)
    val lDown = stringResource(R.string.hotspot_field_download)
    val lNoUsage = stringResource(R.string.arch_stat_no_usage)
    val lEnabled = stringResource(R.string.arch_filter_enabled)
    val lDisabled = stringResource(R.string.arch_filter_disabled)
    val lPending = stringResource(R.string.arch_filter_pending)
    val lRestored = stringResource(R.string.arch_filter_restored)
    val lUnknown = stringResource(R.string.arch_unavailable)

    val ext = LocalMgtikExtendedColors.current
    val filtering = query.text.isNotBlank() || query.filter.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            // مؤشرات الأرشيف هي نفسها مرشّحات الحالة (نقر = تصفية، نقر ثانٍ = إلغاء)؛ الأرقام من قاعدة البيانات المحلية لا تقدير
            stats?.let { s ->
                fun toggle(key: String) = vm.setFilter(if (query.filter == key) "" else key)
                HotspotKpiStrip {
                    HotspotKpiTile(lTotal, s.total.toString(), MaterialTheme.colorScheme.primary, query.filter.isEmpty()) { vm.setFilter("") }
                    HotspotKpiTile(lEnabled, (s.enabled ?: 0).toString(), ext.success, query.filter == "ENABLED") { toggle("ENABLED") }
                    HotspotKpiTile(lDisabled, (s.disabled ?: 0).toString(), ext.orange, query.filter == "DISABLED") { toggle("DISABLED") }
                    HotspotKpiTile(lPending, (s.pending ?: 0).toString(), ext.warning, query.filter == "PENDING") { toggle("PENDING") }
                    HotspotKpiTile(lRestored, (s.restored ?: 0).toString(), ext.info, query.filter == "RESTORED") { toggle("RESTORED") }
                }
            }
            HotspotSearchRow(query.text, vm::setText, stringResource(R.string.hui_search_archive), activeFilters = 0, onOpenFilters = null)
            stats?.let { s ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$lUp: ${formatLimitBytes(context, s.bytesIn ?: 0)} · $lDown: ${formatLimitBytes(context, s.bytesOut ?: 0)}",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
                    )
                    IconButton(enabled = s.total > 0, onClick = {
                        scope.launch {
                            val profiles = vm.profileCounts().joinToString("\n") { "  ${it.profile ?: lUnknown}: ${it.n}" }
                            clipboard.setText(AnnotatedString(
                                "$lTotal: ${s.total}\n$lUp: ${formatLimitBytes(context, s.bytesIn ?: 0)}\n$lDown: ${formatLimitBytes(context, s.bytesOut ?: 0)}\n" +
                                    "$lNoUsage: ${s.noUsage ?: 0}\n$lEnabled: ${s.enabled ?: 0}\n$lDisabled: ${s.disabled ?: 0}\n" +
                                    "$lPending: ${s.pending ?: 0}\n$lRestored: ${s.restored ?: 0}\n$profiles"
                            ))
                        }
                    }) { Icon(Icons.Default.Analytics, stringResource(R.string.arch_copy_stats)) }
                }
            }
        }
        ui.messageResId?.let { res ->
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(Dimens.RadiusMD),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding)
            ) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(res, *ui.messageArgs.toTypedArray()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    ui.failures.take(5).forEach { Text("${it.username}: ${restoreReason(it.reason)}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = vm::clearMessage) { Text(stringResource(R.string.common_close)) }
                }
            }
        }
        if (copyLimited) Text(
            stringResource(R.string.arch_copy_limit_fmt, COPY_LIMIT), color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)
        )
        val list = page
        when {
            list == null -> MgtikSkeletonList(modifier = Modifier.padding(Dimens.ScreenHorizontalPadding))
            list.isEmpty() && filtering -> MgtikEmptyStateWithAction(
                icon = Icons.Default.SearchOff, title = stringResource(R.string.ds_empty_filtered_title), hint = stringResource(R.string.ds_empty_filtered_hint),
                actionLabel = stringResource(R.string.ds_empty_clear_filters), onAction = { vm.setText(""); vm.setFilter("") },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            list.isEmpty() -> MgtikEmptyStateWithAction(
                icon = Icons.Default.Inventory2, title = stringResource(R.string.arch_empty), hint = stringResource(R.string.hui_archive_empty_hint),
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            else -> LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
            ) {
                items(list, key = { it.archiveId }) { e ->
                    MgtikListItem(
                        title = e.username,
                        overline = e.profile,
                        supportingLines = listOf(time(e.archivedAt)),
                        badges = {
                            if (e.deleteState == HotspotArchiveEntity.PENDING) MgtikStatusChip(lPending, StatusTone.WARNING)
                            if (e.restoredAt != null) MgtikStatusChip(lRestored, StatusTone.SUCCESS)
                            if (e.disabled == true) MgtikStatusChip(lDisabled, StatusTone.NEUTRAL)
                        },
                        onClick = { if (ui.selected.isNotEmpty()) vm.toggle(e.archiveId) else details = e },
                        onLongClick = { vm.toggle(e.archiveId) },
                        selectionMode = ui.selected.isNotEmpty(), selected = e.archiveId in ui.selected
                    )
                }
                if (list.size >= query.limit) item { LaunchedEffect(query.limit) { vm.loadMore() } }
            }
        }
        if (ui.selected.isNotEmpty() || ui.progress != null) BulkBar(
            selectedCount = ui.selected.size, visibleCount = stats?.total ?: 0, progress = ui.progress,
            onSelectAll = vm::selectAll, onClear = vm::clearSelection,
            actions = listOf(
                MgtikAction(stringResource(R.string.arch_restore), Icons.Default.Restore, { confirmRestore = ui.selected }),
                MgtikAction(stringResource(R.string.arch_copy), Icons.Default.ContentCopy, { copy(ui.selected) }),
                MgtikAction(stringResource(R.string.arch_delete_forever), Icons.Default.DeleteForever, { confirmDelete = ui.selected }, destructive = true)
            )
        )
    }

    details?.let { e ->
        ArchiveDetailsSheet(
            e,
            onRestore = { details = null; vm.loadRouterInfo(); review = e },
            onCopy = { copy(listOf(e.archiveId)) },
            onDelete = { details = null; confirmDelete = setOf(e.archiveId) },
            onDismiss = { details = null }
        )
    }
    review?.let { e ->
        RestoreReviewSheet(e, ui.routerNames, ui.routerProfiles, ui.busy, onConfirm = { review = null; vm.restore(listOf(it)) }, onDismiss = { review = null })
    }
    confirmRestore?.let { ids ->
        MgtikConfirmSheet(
            title = stringResource(R.string.arch_restore_confirm_fmt, ids.size),
            body = stringResource(R.string.arch_restore_note),
            confirmLabel = stringResource(R.string.arch_restore),
            onConfirm = { confirmRestore = null; scope.launch { vm.restore(vm.rows(ids).map(RestoreDraft::from)) } },
            onDismiss = { confirmRestore = null }
        )
    }
    confirmDelete?.let { ids ->
        MgtikConfirmSheet(
            title = stringResource(R.string.arch_delete_confirm_fmt, ids.size),
            body = stringResource(R.string.arch_delete_body),
            confirmLabel = stringResource(R.string.arch_delete_forever), destructive = true,
            onConfirm = { confirmDelete = null; vm.deletePermanently(ids) }, onDismiss = { confirmDelete = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveDetailsSheet(e: HotspotArchiveEntity, onRestore: () -> Unit, onCopy: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var showPassword by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val na = stringResource(R.string.arch_unavailable)
    fun bytes(v: Long?) = v?.let { formatLimitBytes(context, it) }
    val rows = listOf(
        stringResource(R.string.hotspot_field_password) to (if (showPassword) e.password else e.password?.let { "••••••" }),
        stringResource(R.string.hotspot_field_profile) to e.profile,
        stringResource(R.string.hotspot_field_comment) to e.comment,
        stringResource(R.string.hotspot_field_server) to e.server,
        stringResource(R.string.hotspot_field_limit_uptime) to e.limitUptime,
        stringResource(R.string.hotspot_field_limit_bytes) to bytes(e.limitBytesTotal),
        stringResource(R.string.arch_uptime_used) to e.uptime,
        stringResource(R.string.hotspot_field_upload) to bytes(e.bytesIn),
        stringResource(R.string.hotspot_field_download) to bytes(e.bytesOut),
        stringResource(R.string.arch_created_at) to null,
        stringResource(R.string.arch_archived_at) to time(e.archivedAt),
        stringResource(R.string.arch_router) to e.routerKey
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(e.username, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(k, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(v?.ifBlank { na } ?: na, fontWeight = FontWeight.Medium)
                }
            }
            // كل ما أعاده الراوتر كما هو (للمستخدم ولملفه وقت الأرشفة)؛ يحوي كلمة المرور فلا يظهر إلا مع إظهارها
            if (showPassword) {
                Text(e.userJson, style = MaterialTheme.typography.bodySmall)
                e.profileJson?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedButton(onClick = { showPassword = !showPassword }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (showPassword) R.string.hotspot_action_hide_password else R.string.hotspot_action_show_password))
            }
            Button(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.arch_restore)) }
            OutlinedButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.arch_copy)) }
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.arch_delete_forever), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RestoreReviewSheet(
    e: HotspotArchiveEntity, routerNames: Set<String>?, routerProfiles: List<String>?, busy: Boolean,
    onConfirm: (RestoreDraft) -> Unit, onDismiss: () -> Unit
) {
    var d by remember(e) { mutableStateOf(RestoreDraft.from(e)) }
    val conflict = routerNames != null && d.name.lowercase() in routerNames
    val badProfile = routerProfiles != null && d.profile.isNotBlank() && d.profile !in routerProfiles
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(stringResource(R.string.arch_review_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.arch_restore_note), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                d.name, { d = d.copy(name = it) }, label = { Text(stringResource(R.string.hotspot_field_name)) }, isError = conflict,
                supportingText = if (conflict) ({ Text(stringResource(R.string.arch_err_name_exists)) }) else null, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                d.password.orEmpty(), { d = d.copy(password = it) }, label = { Text(stringResource(R.string.hotspot_field_password)) },
                supportingText = if (d.password == null) ({ Text(stringResource(R.string.arch_err_password)) }) else null, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                d.profile, { d = d.copy(profile = it) }, label = { Text(stringResource(R.string.hotspot_field_profile)) }, isError = badProfile,
                supportingText = if (badProfile) ({ Text(stringResource(R.string.arch_err_profile_missing)) }) else null, modifier = Modifier.fillMaxWidth()
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                routerProfiles.orEmpty().forEach { n -> FilterChip(selected = d.profile == n, onClick = { d = d.copy(profile = n) }, label = { Text(n) }) }
            }
            OutlinedTextField(d.comment, { d = d.copy(comment = it) }, label = { Text(stringResource(R.string.hotspot_field_comment)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(d.limitUptime, { d = d.copy(limitUptime = it) }, label = { Text(stringResource(R.string.hotspot_field_limit_uptime)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(d.limitBytesTotal, { d = d.copy(limitBytesTotal = it) }, label = { Text(stringResource(R.string.hotspot_field_limit_bytes_hint)) }, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { onConfirm(d) }, modifier = Modifier.fillMaxWidth(),
                enabled = !busy && d.name.isNotBlank() && d.password != null && !conflict && !badProfile
            ) { Text(stringResource(R.string.arch_restore)) }
        }
    }
}
